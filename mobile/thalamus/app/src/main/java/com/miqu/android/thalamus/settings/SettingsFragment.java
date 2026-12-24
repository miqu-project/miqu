package com.miqu.android.thalamus.settings;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.vision.TessDataManager;
import com.miqu.android.thalamus.location.LocationFeatureHelper;
import com.miqu.android.thalamus.search.MediaStoreFileSearch;

import java.util.Arrays;
import java.util.Locale;

/**
 * Pure Material 3 multi-screen settings router backed directly by {@link SharedPreferences}.
 * Delegates individual section UIs to {@link SettingsSystemSections} and {@link SettingsToolsSections}.
 */
public class SettingsFragment extends Fragment {

    private MediaStoreFileSearch fileIndexer;
    private SettingsSystemSections systemSections;
    private SettingsToolsSections toolsSections;
    private String currentSection;

    private ActivityResultLauncher<Intent> tesseractPickerLauncher;
    private ActivityResultLauncher<Intent> allFilesPermissionLauncher;
    private ActivityResultLauncher<String> readStoragePermissionLauncher;
    private ActivityResultLauncher<String[]> runtimePermissionLauncher;
    private String lastRequestedPermission;
    private boolean pendingEnableGpsAfterPermission;

    private SettingsUiHelper.RowHolder rootAssistantRow, rootPermissionsRow, rootLocationRow;
    private SettingsUiHelper.RowHolder rootSearchRow, rootWebRow, rootAiRow;
    private SettingsUiHelper.RowHolder rootTranslateRow, rootDefineRow, rootLensRow;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Bundle args = getArguments();
        currentSection = args != null ? args.getString(SettingsActivity.EXTRA_SECTION) : null;
        fileIndexer = new MediaStoreFileSearch(requireContext());
        systemSections = new SettingsSystemSections(this, fileIndexer);
        toolsSections = new SettingsToolsSections(this, fileIndexer);

        tesseractPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) {
                            toolsSections.importTesseractFromUri(uri);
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
            toolsSections.buildSearchSection(column);
        } else if (SettingsActivity.SECTION_WEB_SEARCH.equals(currentSection)) {
            toolsSections.buildWebSearchSection(column);
        } else if (SettingsActivity.SECTION_AI.equals(currentSection)) {
            toolsSections.buildAiSection(column);
        } else if (SettingsActivity.SECTION_TRANSLATE.equals(currentSection)) {
            toolsSections.buildTranslationSection(column);
        } else if (SettingsActivity.SECTION_DEFINE.equals(currentSection)) {
            toolsSections.buildDefineSection(column);
        } else if (SettingsActivity.SECTION_LENS.equals(currentSection)) {
            toolsSections.buildLensSection(column);
        } else if (SettingsActivity.SECTION_ASSISTANT.equals(currentSection)) {
            systemSections.buildAssistantSection(column);
        } else if (SettingsActivity.SECTION_PERMISSIONS.equals(currentSection)) {
            systemSections.buildPermissionsSection(column);
        } else if (SettingsActivity.SECTION_LOCATION.equals(currentSection)) {
            systemSections.buildLocationSection(column);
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
                "Web Search", "Search engine, custom URL",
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
        Context ctx = requireContext();
        SharedPreferences prefs = getPrefs();
        if (rootAssistantRow != null) {
            int done = systemSections.countConfiguredAssistantDefaults(ctx);
            rootAssistantRow.setSummary(done == 4
                    ? "All 4 defaults configured ✓"
                    : done + " of 4 defaults configured");
        }
        if (rootPermissionsRow != null) {
            int[] counts = systemSections.countGrantedPermissions(ctx);
            rootPermissionsRow.setSummary(counts[0] == counts[1]
                    ? "All " + counts[1] + " permissions granted ✓"
                    : counts[0] + " of " + counts[1] + " permissions granted");
        }
        if (rootLocationRow != null) {
            LocationFeatureHelper.ResolvedLocation resolved = LocationFeatureHelper.resolveLocation(ctx);
            String tz = LocationFeatureHelper.resolveTimeZoneId(ctx);
            if (resolved != null) {
                rootLocationRow.setSummary(String.format(Locale.US,
                        "%s (%.2f, %.2f) • %s",
                        resolved.source, resolved.latitude, resolved.longitude, tz));
            } else if (prefs.getBoolean(ThalamusContract.KEY_USE_GPS_LOCATION, false)) {
                rootLocationRow.setSummary("GPS enabled (waiting for fix or permission) • " + tz);
            } else {
                rootLocationRow.setSummary("Not configured — sunrise/sunset needs coordinates or GPS");
            }
        }
        if (rootSearchRow != null) {
            int count = fileIndexer.getFileCount();
            rootSearchRow.setSummary(count > 0
                    ? "MediaStore files: " + count
                    : "Direct focus and MediaStore file search");
        }
        if (rootWebRow != null) {
            boolean useCustom = prefs.getBoolean(ThalamusContract.KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false);
            String engine = useCustom
                    ? "Custom URL"
                    : prefs.getString(ThalamusContract.KEY_SELECTED_SEARCH_ENGINE_BROWSER, "duck");
            rootWebRow.setSummary("Browser • " + engine);
        }
        if (rootAiRow != null) {
            String provider = prefs.getString(ThalamusContract.KEY_SELECTED_AI_PROVIDER, "");
            if (!TextUtils.isEmpty(provider)) {
                String[] labels = getResources().getStringArray(R.array.ai_provider_entries);
                String[] values = getResources().getStringArray(R.array.ai_provider_values);
                int idx = Arrays.asList(values).indexOf(provider);
                String display = idx >= 0 && idx < labels.length ? labels[idx] : provider;
                rootAiRow.setSummary("Provider: " + display);
            } else {
                rootAiRow.setSummary("Default provider, API keys, models");
            }
        }
        if (rootTranslateRow != null) {
            String engine = prefs.getString(ThalamusContract.KEY_SAVED_TRANSLATION_ENGINE, "google");
            String lang = prefs.getString(ThalamusContract.KEY_SAVED_TRANSLATE_TARGET_LANG_NAME, "Assamese");
            rootTranslateRow.setSummary(engine + " • " + lang);
        }
        if (rootDefineRow != null) {
            int enabledCount = (prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_PHONETICS, true) ? 1 : 0)
                    + (prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_EXAMPLES, true) ? 1 : 0)
                    + (prefs.getBoolean(ThalamusContract.KEY_DEFINE_SHOW_SYNONYMS, true) ? 1 : 0);
            rootDefineRow.setSummary(enabledCount + " of 3 display sections enabled");
        }
        if (rootLensRow != null) {
            rootLensRow.setSummary(TessDataManager.isInstalled(ctx)
                    ? "Tesseract OCR ready ✓"
                    : "Offline OCR setup required");
        }
    }

    // -------------------------------------------------------------------------
    // Section Hooks (package-private for section builders)
    // -------------------------------------------------------------------------

    SharedPreferences getPrefs() {
        return requireContext().getSharedPreferences(ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
    }

    void openSection(@NonNull String section) {
        if (getActivity() instanceof SettingsActivity) {
            ((SettingsActivity) getActivity()).openSection(section);
        }
    }

    void launchTesseractPicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        tesseractPickerLauncher.launch(Intent.createChooser(intent, "Select eng.traineddata"));
    }

    void requestRuntimePermission(@NonNull String[] permissions) {
        for (String perm : permissions) {
            if (ContextCompat.checkSelfPermission(requireContext(), perm)
                    == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(requireContext(), "Already granted", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        lastRequestedPermission = permissions[0];
        runtimePermissionLauncher.launch(permissions);
    }

    void launchSinglePermission(@NonNull String permission) {
        lastRequestedPermission = permission;
        runtimePermissionLauncher.launch(new String[]{permission});
    }

    void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
            allFilesPermissionLauncher.launch(intent);
        } else {
            readStoragePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
    }

    void requestLocationForGpsToggle() {
        pendingEnableGpsAfterPermission = true;
        lastRequestedPermission = Manifest.permission.ACCESS_FINE_LOCATION;
        runtimePermissionLauncher.launch(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        });
    }

    void clearPendingGpsToggle() {
        pendingEnableGpsAfterPermission = false;
    }

    void openAppInfoSettings() {
        try {
            startActivity(new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().getPackageName(), null)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), "Unable to open App Info", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshCurrentSection() {
        if (!isAdded()) return;
        if (currentSection == null) {
            updateRootSummaries();
        } else if (SettingsActivity.SECTION_SEARCH.equals(currentSection)) {
            toolsSections.updateFileIndexingStatus();
        } else if (SettingsActivity.SECTION_DEFINE.equals(currentSection)) {
            toolsSections.updateDefineCacheStatus();
        } else if (SettingsActivity.SECTION_LENS.equals(currentSection)) {
            toolsSections.updateTesseractStatus();
        } else if (SettingsActivity.SECTION_ASSISTANT.equals(currentSection)) {
            systemSections.updateAssistantStatuses();
        } else if (SettingsActivity.SECTION_PERMISSIONS.equals(currentSection)) {
            systemSections.updatePermissionsStatuses();
        } else if (SettingsActivity.SECTION_LOCATION.equals(currentSection)) {
            systemSections.updateLocationPreferencesStatus();
        }
    }

    private void refreshPermissionScreens() {
        if (SettingsActivity.SECTION_LOCATION.equals(currentSection)
                && pendingEnableGpsAfterPermission
                && LocationFeatureHelper.hasLocationPermission(requireContext())) {
            getPrefs().edit().putBoolean(ThalamusContract.KEY_USE_GPS_LOCATION, true).apply();
            systemSections.markGpsEnabledOnSwitch();
        }
        pendingEnableGpsAfterPermission = false;
        refreshCurrentSection();
    }

    private void showOpenAppInfoDialog(String title, String message) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Open App Info", (d, w) -> openAppInfoSettings())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
