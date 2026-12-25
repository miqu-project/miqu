package com.miqu.android.thalamus.settings;

import android.Manifest;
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
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.service.VoiceModePreferences;
import com.miqu.android.thalamus.location.LocationFeatureHelper;
import com.miqu.android.thalamus.search.MediaStoreFileSearch;

import java.util.Arrays;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Builds and refreshes the Assistant & Headset, Permissions, and Location & Sun Times
 * settings sections.
 */
final class SettingsSystemSections {

    private final SettingsFragment fragment;
    private final MediaStoreFileSearch fileIndexer;

    @Nullable private SettingsUiHelper.HeroCard assistantHero;
    @Nullable private SettingsUiHelper.RowHolder assistantDefaultRow;
    @Nullable private SettingsUiHelper.RowHolder assistantHandsFreeRow;
    @Nullable private SettingsUiHelper.RowHolder assistantWebSearchRow;
    @Nullable private SettingsUiHelper.RowHolder assistantVoiceCmdRow;

    @Nullable private SettingsUiHelper.HeroCard permissionsHero;
    @Nullable private SettingsUiHelper.RowHolder permAllFilesRow, permMicRow, permCameraRow;
    @Nullable private SettingsUiHelper.RowHolder permContactsRow, permSmsRow, permPhoneRow;
    @Nullable private SettingsUiHelper.RowHolder permLocationRow, permNotifRow, permTermuxRow;

    @Nullable private SettingsUiHelper.HeroCard locationHero;
    @Nullable private SettingsUiHelper.SwitchHolder locationGpsSwitch;
    @Nullable private SettingsUiHelper.RowHolder locationGpsPermRow, locationLatRow, locationLonRow, locationTzRow;

    SettingsSystemSections(@NonNull SettingsFragment fragment, @NonNull MediaStoreFileSearch fileIndexer) {
        this.fragment = fragment;
        this.fileIndexer = fileIndexer;
    }

    // -------------------------------------------------------------------------
    // Assistant & Headset
    // -------------------------------------------------------------------------

    void buildAssistantSection(@NonNull LinearLayout col) {
        Context ctx = fragment.requireContext();
        SharedPreferences prefs = fragment.getPrefs();

        assistantHero = SettingsUiHelper.addHeroCard(col, R.drawable.ic_assistant,
                "Assistant & headset setup", "Checking trigger defaults...");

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
                "Screen off / locked headset", "Used when screen is off or locked",
                R.drawable.ic_chevron_right,
                v -> handleActionDefaultClick(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE));
        SettingsUiHelper.addDivider(headsetCard, true);
        assistantWebSearchRow = SettingsUiHelper.addRow(headsetCard, R.drawable.ic_widget_mic,
                "Screen on / unlocked headset", "Used when screen is on and unlocked",
                R.drawable.ic_chevron_right,
                v -> handleActionDefaultClick(RecognizerIntent.ACTION_WEB_SEARCH));
        SettingsUiHelper.addDivider(headsetCard, true);
        assistantVoiceCmdRow = SettingsUiHelper.addRow(headsetCard, R.drawable.ic_mic,
                "Bluetooth voice command", "Used by some Bluetooth headsets",
                R.drawable.ic_chevron_right,
                v -> handleActionDefaultClick(Intent.ACTION_VOICE_COMMAND));

        SettingsUiHelper.addSectionHeader(col, "Voice & Speech", false);
        LinearLayout voiceCard = SettingsUiHelper.addCardGroup(col);
        SettingsUiHelper.addSwitchRow(voiceCard, R.drawable.ic_speaking_person,
                "Voice mode",
                "Speak responses aloud automatically when screen is on",
                VoiceModePreferences.getVoiceMode(ctx),
                newVal -> {
                    VoiceModePreferences.setVoiceMode(ctx, newVal);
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
                    SettingsUiHelper.showListPickerSheet(ctx, "Speech recognition language",
                            langLabels, idx, pos -> {
                                prefs.edit().putString(
                                        ThalamusContract.KEY_VOICE_RECOGNITION_LANG, langValues[pos]).apply();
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
                v -> SettingsUiHelper.showTextInputDialog(ctx,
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
                                Toast.makeText(ctx, "Enter a valid number", Toast.LENGTH_SHORT).show();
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
        boolean watchReady = ctx.getPackageManager().resolveService(watchHeadless, 0) != null;
        SettingsUiHelper.RowHolder watchRow = SettingsUiHelper.addRow(ecoCard, R.drawable.ic_app,
                "Watch headless playback",
                watchReady
                        ? "Connected ✓ — \"play ...\" runs headlessly in Miqu Watch with feedback"
                        : "Watch not installed — \"play ...\" falls back to YouTube / YouTube Music",
                0, null);
        watchRow.setStatusBadge(watchReady);
        SettingsUiHelper.addDivider(ecoCard, true);

        Intent newsBriefingIntent = new Intent(ThalamusContract.NEWS_ACTION_BRIEFING_SETTINGS);
        newsBriefingIntent.setPackage(ThalamusContract.NEWS_PACKAGE);
        boolean newsReady = ctx.getPackageManager().resolveActivity(newsBriefingIntent, 0) != null;
        SettingsUiHelper.RowHolder newsRow = SettingsUiHelper.addRow(ecoCard, R.drawable.ic_app,
                "News briefing settings",
                newsReady
                        ? "Open briefing settings in Miqu News"
                        : "Miqu News is not installed",
                R.drawable.ic_chevron_right,
                v -> {
                    if (newsReady) {
                        try {
                            fragment.startActivity(newsBriefingIntent);
                        } catch (ActivityNotFoundException e) {
                            Toast.makeText(ctx, "Unable to open News briefing settings", Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        Toast.makeText(ctx, "Miqu News is not installed", Toast.LENGTH_SHORT).show();
                    }
                });
        newsRow.setStatusBadge(newsReady);
        SettingsUiHelper.addDivider(ecoCard, true);

        String currentTermuxDir = prefs.getString(
                ThalamusContract.KEY_TERMUX_SCRIPT_DIR,
                ThalamusContract.DEFAULT_TERMUX_SCRIPT_DIR);
        final SettingsUiHelper.RowHolder[] termuxDirRow = new SettingsUiHelper.RowHolder[1];
        termuxDirRow[0] = SettingsUiHelper.addRow(ecoCard, R.drawable.ic_settings,
                "Termux script folder",
                "~/" + currentTermuxDir + "/",
                R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(ctx,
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

    void updateAssistantStatuses() {
        if (!fragment.isAdded() || assistantHero == null) return;
        Context ctx = fragment.requireContext();
        boolean defaultAssistant = isDefaultAssistant(ctx);
        int done = countConfiguredAssistantDefaults(ctx);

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

    int countConfiguredAssistantDefaults(@NonNull Context context) {
        return (isDefaultAssistant(context) ? 1 : 0)
                + (isActionDefaultThalamus(context, RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE) ? 1 : 0)
                + (isActionDefaultThalamus(context, Intent.ACTION_VOICE_COMMAND) ? 1 : 0)
                + (isActionDefaultThalamus(context, RecognizerIntent.ACTION_WEB_SEARCH) ? 1 : 0);
    }

    // -------------------------------------------------------------------------
    // Permissions
    // -------------------------------------------------------------------------

    void buildPermissionsSection(@NonNull LinearLayout col) {
        Context ctx = fragment.requireContext();
        permissionsHero = SettingsUiHelper.addHeroCard(col, R.drawable.ic_settings,
                "App permissions",
                "Thalamus only requests permissions for features you use. Tap any permission below to grant or manage it.");

        SettingsUiHelper.addSectionHeader(col, "Storage & Indexing", false);
        LinearLayout storageCard = SettingsUiHelper.addCardGroup(col);
        permAllFilesRow = SettingsUiHelper.addRow(storageCard, R.drawable.ic_file,
                "All files access", "Checking...", R.drawable.ic_chevron_right, v -> {
                    if (fileIndexer.hasStoragePermission()) {
                        Toast.makeText(ctx, "All files access already granted", Toast.LENGTH_SHORT).show();
                    } else {
                        fragment.requestStoragePermission();
                    }
                });

        SettingsUiHelper.addSectionHeader(col, "Voice, Camera & Assistant", false);
        LinearLayout mediaCard = SettingsUiHelper.addCardGroup(col);
        permMicRow = SettingsUiHelper.addRow(mediaCard, R.drawable.ic_mic,
                "Microphone", "Checking...", R.drawable.ic_chevron_right,
                v -> fragment.requestRuntimePermission(new String[]{Manifest.permission.RECORD_AUDIO}));
        SettingsUiHelper.addDivider(mediaCard, true);
        permCameraRow = SettingsUiHelper.addRow(mediaCard, R.drawable.ic_lens,
                "Camera", "Checking...", R.drawable.ic_chevron_right,
                v -> fragment.requestRuntimePermission(new String[]{Manifest.permission.CAMERA}));

        SettingsUiHelper.addSectionHeader(col, "Contacts, Messages & Calls", false);
        LinearLayout commCard = SettingsUiHelper.addCardGroup(col);
        permContactsRow = SettingsUiHelper.addRow(commCard, R.drawable.ic_contact,
                "Contacts", "Checking...", R.drawable.ic_chevron_right,
                v -> fragment.requestRuntimePermission(new String[]{Manifest.permission.READ_CONTACTS}));
        SettingsUiHelper.addDivider(commCard, true);
        permSmsRow = SettingsUiHelper.addRow(commCard, R.drawable.ic_message,
                "SMS messages", "Checking...", R.drawable.ic_chevron_right,
                v -> fragment.requestRuntimePermission(new String[]{Manifest.permission.READ_SMS}));
        SettingsUiHelper.addDivider(commCard, true);
        permPhoneRow = SettingsUiHelper.addRow(commCard, R.drawable.ic_phone,
                "Phone calls", "Checking...", R.drawable.ic_chevron_right,
                v -> fragment.requestRuntimePermission(new String[]{Manifest.permission.CALL_PHONE}));

        SettingsUiHelper.addSectionHeader(col, "Location & Notifications", false);
        LinearLayout locCard = SettingsUiHelper.addCardGroup(col);
        permLocationRow = SettingsUiHelper.addRow(locCard, R.drawable.ic_location,
                "Location", "Checking...", R.drawable.ic_chevron_right,
                v -> fragment.requestRuntimePermission(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }));
        SettingsUiHelper.addDivider(locCard, true);
        permNotifRow = SettingsUiHelper.addRow(locCard, R.drawable.ic_info,
                "Notifications", "Checking...", R.drawable.ic_chevron_right, v -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        if (isPermissionGranted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
                            Toast.makeText(ctx, "Notifications already granted", Toast.LENGTH_SHORT).show();
                        } else {
                            fragment.launchSinglePermission(Manifest.permission.POST_NOTIFICATIONS);
                        }
                    } else {
                        fragment.openAppInfoSettings();
                    }
                });

        SettingsUiHelper.addSectionHeader(col, "Advanced", false);
        LinearLayout advCard = SettingsUiHelper.addCardGroup(col);
        permTermuxRow = SettingsUiHelper.addRow(advCard, R.drawable.ic_settings,
                "Termux command execution", "Checking...", R.drawable.ic_chevron_right, v -> {
                    if (!isPackageInstalled(ctx, "com.termux")) {
                        Toast.makeText(ctx, "Termux is not installed", Toast.LENGTH_SHORT).show();
                    } else if (isPermissionGranted(ctx, "com.termux.permission.RUN_COMMAND")) {
                        Toast.makeText(ctx, "Termux permission already granted", Toast.LENGTH_SHORT).show();
                    } else {
                        fragment.launchSinglePermission("com.termux.permission.RUN_COMMAND");
                    }
                });
        SettingsUiHelper.addDivider(advCard, true);
        SettingsUiHelper.addRow(advCard, R.drawable.ic_app,
                "Open system App Info",
                "Manage all app permissions and defaults in Android Settings",
                R.drawable.ic_chevron_right,
                v -> fragment.openAppInfoSettings());

        updatePermissionsStatuses();
    }

    void updatePermissionsStatuses() {
        if (!fragment.isAdded() || permissionsHero == null) return;
        Context ctx = fragment.requireContext();
        int[] counts = countGrantedPermissions(ctx);
        permissionsHero.setHighlighted(counts[0] == counts[1]);
        permissionsHero.title.setText(counts[0] == counts[1]
                ? "All " + counts[1] + " permissions granted ✓"
                : counts[0] + " of " + counts[1] + " permissions granted");

        applyPermStatus(permAllFilesRow, fileIndexer.hasStoragePermission(),
                "Granted ✓ — Used to scan and index device files for search",
                "Needed to scan and index device files. Tap to grant.");
        applyPermStatus(permMicRow, isPermissionGranted(ctx, Manifest.permission.RECORD_AUDIO),
                "Granted ✓ — Used for voice search, assistant, and speech recognition",
                "Used for voice search and assistant. Tap to grant.");
        applyPermStatus(permCameraRow, isPermissionGranted(ctx, Manifest.permission.CAMERA),
                "Granted ✓ — Used by Thalamus Lens for visual search and OCR",
                "Used by Thalamus Lens for visual search and OCR. Tap to grant.");
        applyPermStatus(permContactsRow, isPermissionGranted(ctx, Manifest.permission.READ_CONTACTS),
                "Granted ✓ — Shows matching contacts in search suggestions",
                "Used to search your contacts. Tap to grant.");
        applyPermStatus(permSmsRow, isPermissionGranted(ctx, Manifest.permission.READ_SMS),
                "Granted ✓ — Shows matching SMS messages in search suggestions",
                "Used to search your SMS messages. Tap to grant.");
        applyPermStatus(permPhoneRow, isPermissionGranted(ctx, Manifest.permission.CALL_PHONE),
                "Granted ✓ — Enables one-tap calling from contact suggestions",
                "Used for one-tap calling from contacts. Tap to grant.");
        applyPermStatus(permLocationRow, LocationFeatureHelper.hasLocationPermission(ctx),
                "Granted ✓ — Used for sunrise and sunset calculation when GPS is enabled",
                "Used for sunrise and sunset calculation when GPS is enabled. Tap to grant.");

        boolean notifGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? isPermissionGranted(ctx, Manifest.permission.POST_NOTIFICATIONS)
                : NotificationManagerCompat.from(ctx).areNotificationsEnabled();
        applyPermStatus(permNotifRow, notifGranted,
                "Granted ✓ — Shows file indexing progress and assistant status",
                "Used for file indexing progress. Tap to grant.");

        if (permTermuxRow != null) {
            if (!isPackageInstalled(ctx, "com.termux")) {
                permTermuxRow.setSummary("Optional — Termux is not installed");
                permTermuxRow.setStatusBadge(false);
            } else {
                applyPermStatus(permTermuxRow, isPermissionGranted(ctx, "com.termux.permission.RUN_COMMAND"),
                        "Granted ✓ — Allows running Termux commands from assistant",
                        "Optional: allows running Termux commands. Tap to grant.");
            }
        }
    }

    int[] countGrantedPermissions(@NonNull Context ctx) {
        int total = 8;
        int granted = 0;
        if (fileIndexer.hasStoragePermission()) granted++;
        if (isPermissionGranted(ctx, Manifest.permission.RECORD_AUDIO)) granted++;
        if (isPermissionGranted(ctx, Manifest.permission.CAMERA)) granted++;
        if (isPermissionGranted(ctx, Manifest.permission.READ_CONTACTS)) granted++;
        if (isPermissionGranted(ctx, Manifest.permission.READ_SMS)) granted++;
        if (isPermissionGranted(ctx, Manifest.permission.CALL_PHONE)) granted++;
        if (LocationFeatureHelper.hasLocationPermission(ctx)) granted++;
        boolean notifGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? isPermissionGranted(ctx, Manifest.permission.POST_NOTIFICATIONS)
                : NotificationManagerCompat.from(ctx).areNotificationsEnabled();
        if (notifGranted) granted++;
        return new int[]{granted, total};
    }

    // -------------------------------------------------------------------------
    // Location & Sun Times
    // -------------------------------------------------------------------------

    void buildLocationSection(@NonNull LinearLayout col) {
        Context ctx = fragment.requireContext();
        SharedPreferences prefs = fragment.getPrefs();

        locationHero = SettingsUiHelper.addHeroCard(col, R.drawable.ic_sunrise,
                "Sunrise & Sunset Calculation", "Checking current configuration...");
        locationHero.card.setOnClickListener(v -> {
            updateLocationPreferencesStatus();
            Toast.makeText(ctx, "Location status refreshed", Toast.LENGTH_SHORT).show();
        });

        SettingsUiHelper.addSectionHeader(col, "GPS Location", false);
        LinearLayout gpsCard = SettingsUiHelper.addCardGroup(col);
        locationGpsSwitch = SettingsUiHelper.addSwitchRow(gpsCard, R.drawable.ic_location,
                "Use device GPS location",
                "Uses device GPS/network location when permitted (falls back to manual coordinates if no GPS fix yet)",
                prefs.getBoolean(ThalamusContract.KEY_USE_GPS_LOCATION, false),
                enable -> {
                    if (enable && !LocationFeatureHelper.hasLocationPermission(ctx)) {
                        fragment.requestLocationForGpsToggle();
                        return false;
                    }
                    fragment.clearPendingGpsToggle();
                    prefs.edit().putBoolean(ThalamusContract.KEY_USE_GPS_LOCATION, enable).apply();
                    updateLocationPreferencesStatus();
                    return true;
                });
        SettingsUiHelper.addDivider(gpsCard, true);
        locationGpsPermRow = SettingsUiHelper.addRow(gpsCard, R.drawable.ic_settings,
                "Location permission", "Checking...", R.drawable.ic_chevron_right,
                v -> fragment.requestRuntimePermission(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }));

        SettingsUiHelper.addSectionHeader(col, "Manual Coordinates & Time Zone", false);
        LinearLayout manualCard = SettingsUiHelper.addCardGroup(col);
        locationLatRow = addCoordinateRow(manualCard, prefs, "Latitude", "Enter latitude",
                "Decimal degrees between -90 and 90 (e.g. 26.33 for North, -33.86 for South). Leave blank if using GPS.",
                ThalamusContract.KEY_MANUAL_LATITUDE, -90.0, 90.0);
        SettingsUiHelper.addDivider(manualCard, true);
        locationLonRow = addCoordinateRow(manualCard, prefs, "Longitude", "Enter longitude",
                "Decimal degrees between -180 and 180 (e.g. 90.88 for East, -74.00 for West). Leave blank if using GPS.",
                ThalamusContract.KEY_MANUAL_LONGITUDE, -180.0, 180.0);
        SettingsUiHelper.addDivider(manualCard, true);
        locationTzRow = SettingsUiHelper.addRow(manualCard, R.drawable.ic_sunset,
                "Time zone (optional)", "Device default", R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(ctx,
                        "Enter time zone ID",
                        "IANA time zone ID (e.g. Asia/Kolkata, America/New_York, UTC). Leave blank to use the device's current time zone automatically.",
                        "Time zone ID",
                        prefs.getString(ThalamusContract.KEY_MANUAL_TIMEZONE, ""),
                        value -> {
                            String raw = value.trim();
                            if (!raw.isEmpty() && !LocationFeatureHelper.isValidTimeZoneId(raw)) {
                                Toast.makeText(ctx, "Invalid time zone ID (e.g. Asia/Kolkata, UTC)", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            prefs.edit().putString(ThalamusContract.KEY_MANUAL_TIMEZONE, raw).apply();
                            updateLocationPreferencesStatus();
                        }));

        updateLocationPreferencesStatus();
    }

    void markGpsEnabledOnSwitch() {
        if (locationGpsSwitch != null) {
            locationGpsSwitch.materialSwitch.setChecked(true);
        }
    }

    void updateLocationPreferencesStatus() {
        if (!fragment.isAdded() || locationHero == null) return;
        Context ctx = fragment.requireContext();
        SharedPreferences prefs = fragment.getPrefs();

        applyPermStatus(locationGpsPermRow, LocationFeatureHelper.hasLocationPermission(ctx),
                "Granted ✓ — Device GPS/network location can be read",
                "Not granted — tap to grant Location permission");

        if (locationGpsSwitch != null) {
            boolean useGps = prefs.getBoolean(ThalamusContract.KEY_USE_GPS_LOCATION, false);
            locationGpsSwitch.materialSwitch.setChecked(useGps);
            locationGpsSwitch.setSummary(useGps
                    ? "On — uses device GPS/network location when permitted (falls back to manual coordinates)"
                    : "Off — only manual latitude and longitude below are used");
        }
        if (locationLatRow != null) {
            String lat = prefs.getString(ThalamusContract.KEY_MANUAL_LATITUDE, "");
            locationLatRow.setSummary(lat != null && !lat.trim().isEmpty() ? lat.trim() : "Not set");
        }
        if (locationLonRow != null) {
            String lon = prefs.getString(ThalamusContract.KEY_MANUAL_LONGITUDE, "");
            locationLonRow.setSummary(lon != null && !lon.trim().isEmpty() ? lon.trim() : "Not set");
        }
        if (locationTzRow != null) {
            String tz = prefs.getString(ThalamusContract.KEY_MANUAL_TIMEZONE, "");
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
        } else if (prefs.getBoolean(ThalamusContract.KEY_USE_GPS_LOCATION, false)) {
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
    // Internal Helpers
    // -------------------------------------------------------------------------

    private SettingsUiHelper.RowHolder addCoordinateRow(
            @NonNull LinearLayout card,
            @NonNull SharedPreferences prefs,
            @NonNull String label,
            @NonNull String dialogTitle,
            @NonNull String dialogMessage,
            @NonNull String prefKey,
            double min,
            double max) {
        Context ctx = fragment.requireContext();
        return SettingsUiHelper.addRow(card, R.drawable.ic_location, label, "Not set", R.drawable.ic_pen,
                v -> SettingsUiHelper.showTextInputDialog(ctx, dialogTitle, dialogMessage, label,
                        prefs.getString(prefKey, ""),
                        value -> {
                            String raw = value.trim();
                            if (!raw.isEmpty()) {
                                Double val = LocationFeatureHelper.parseDoubleOrNull(raw);
                                if (val == null || val < min || val > max) {
                                    Toast.makeText(ctx,
                                            label + " must be a number between " + (int) min + " and " + (int) max,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                            }
                            prefs.edit().putString(prefKey, raw).apply();
                            updateLocationPreferencesStatus();
                        }));
    }

    private void updateActionDefaultRow(
            @Nullable SettingsUiHelper.RowHolder row,
            String action,
            String configuredDetail,
            String pickerPrompt) {
        if (row == null) return;
        Context ctx = fragment.requireContext();
        PackageManager pm = ctx.getPackageManager();
        ResolveInfo info = pm.resolveActivity(new Intent(action), PackageManager.MATCH_DEFAULT_ONLY);
        if (info == null || info.activityInfo == null) {
            row.setSummary("No handler available on this device");
            row.setStatusBadge(false);
        } else if (ctx.getPackageName().equals(info.activityInfo.packageName)) {
            row.setSummary("Configured ✓ — " + configuredDetail);
            row.setStatusBadge(true);
        } else if ("android".equals(info.activityInfo.packageName) || info.match == 0) {
            row.setSummary(pickerPrompt);
            row.setStatusBadge(false);
        } else {
            row.setSummary("Currently set to " + info.loadLabel(pm)
                    + ". Tap to clear its defaults, then choose Thalamus → Always.");
            row.setStatusBadge(false);
        }
    }

    private void handleActionDefaultClick(String action) {
        Context ctx = fragment.requireContext();
        PackageManager pm = ctx.getPackageManager();
        ResolveInfo info = pm.resolveActivity(new Intent(action), PackageManager.MATCH_DEFAULT_ONLY);
        if (info == null || info.activityInfo == null) {
            Toast.makeText(ctx, "No handler available for this action", Toast.LENGTH_SHORT).show();
            return;
        }
        String resolvedPackage = info.activityInfo.packageName;
        if (ctx.getPackageName().equals(resolvedPackage)) {
            Toast.makeText(ctx, "Already set to Thalamus", Toast.LENGTH_SHORT).show();
            return;
        }
        if ("android".equals(resolvedPackage) || info.match == 0) {
            try {
                Intent setupIntent = new Intent(action);
                setupIntent.putExtra(ThalamusContract.EXTRA_SETUP_ONLY, true);
                fragment.startActivity(setupIntent);
            } catch (ActivityNotFoundException e) {
                Toast.makeText(ctx, "Unable to open picker", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        new MaterialAlertDialogBuilder(ctx)
                .setTitle("Clear existing default")
                .setMessage("Currently set to " + info.loadLabel(pm)
                        + ".\n\nOpen App Info → Open by default (or Defaults) → Clear defaults, then return here and tap this option again to choose Thalamus → Always.")
                .setPositiveButton("Open App Info", (d, w) -> {
                    try {
                        fragment.startActivity(new Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", resolvedPackage, null)));
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(ctx, "Unable to open App Info", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openDefaultAssistantSettings() {
        try {
            fragment.startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
        } catch (ActivityNotFoundException e) {
            try {
                fragment.startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                Toast.makeText(fragment.requireContext(), "Unable to open system settings", Toast.LENGTH_SHORT).show();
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

    private static String labelForVoiceLang(@Nullable String code, String[] labels, String[] values) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(code)) {
                return labels[i];
            }
        }
        return code != null && !code.isEmpty() ? code : labels[0];
    }

    private static boolean isActionDefaultThalamus(@NonNull Context context, @NonNull String action) {
        ResolveInfo info = context.getPackageManager()
                .resolveActivity(new Intent(action), PackageManager.MATCH_DEFAULT_ONLY);
        return info != null
                && info.activityInfo != null
                && context.getPackageName().equals(info.activityInfo.packageName);
    }

    private static boolean isDefaultAssistant(@NonNull Context context) {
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

    private static boolean isPermissionGranted(@NonNull Context context, @NonNull String permission) {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private static boolean isPackageInstalled(@NonNull Context context, @NonNull String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
