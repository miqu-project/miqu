package com.miqu.android.thalamus.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.assistant.service.AssistantTtsController;
import com.miqu.android.thalamus.assistant.service.VoiceInputService;
import com.miqu.android.thalamus.assistant.service.VoiceModePreferences;

/**
 * Manages voice-mode state, {@link VoiceInputService} startup, RECORD_AUDIO permission prompts,
 * welcome TTS playback, search-bar compression, and send/stop progress UI in VoicePlateActivity.
 */
final class VoicePlateVoiceController {

    static final int RECORD_AUDIO_PERMISSION_REQUEST_CODE = 700;
    private static final String TAG = "VoicePlateVoiceCtrl";

    interface Host {
        void onClearSuggestions();
        void onStatusMessage(@NonNull String status);
    }

    private final Activity activity;
    private final Host host;
    private final AssistantTtsController ttsController;

    @Nullable private MaterialButton voiceIconButton;
    @Nullable private MaterialButton decompressSearchViewButton;
    @Nullable private MaterialButton attachButton;
    @Nullable private MaterialButton submitIcon;
    @Nullable private View voiceModeSpacer;
    @Nullable private View toolModeChipsScroll;
    @Nullable private TextInputEditText inputEditText;
    @Nullable private LinearProgressIndicator progressBar;

    private boolean voiceMode = false;
    private boolean requestInProgress = false;

    VoicePlateVoiceController(@NonNull Activity activity, @NonNull Host host) {
        this.activity = activity;
        this.host = host;
        this.ttsController = new AssistantTtsController(activity);
    }

    void bindViews(
            @Nullable MaterialButton voiceIconButton,
            @Nullable MaterialButton decompressSearchViewButton,
            @Nullable MaterialButton attachButton,
            @Nullable MaterialButton submitIcon,
            @Nullable View voiceModeSpacer,
            @Nullable View toolModeChipsScroll,
            @Nullable TextInputEditText inputEditText,
            @Nullable LinearProgressIndicator progressBar
    ) {
        this.voiceIconButton = voiceIconButton;
        this.decompressSearchViewButton = decompressSearchViewButton;
        this.attachButton = attachButton;
        this.submitIcon = submitIcon;
        this.voiceModeSpacer = voiceModeSpacer;
        this.toolModeChipsScroll = toolModeChipsScroll;
        this.inputEditText = inputEditText;
        this.progressBar = progressBar;

        this.voiceMode = VoiceModePreferences.getVoiceMode(activity);

        if (decompressSearchViewButton != null) {
            decompressSearchViewButton.setVisibility(View.GONE);
            decompressSearchViewButton.setOnClickListener(v -> exitVoiceMode(true));
        }
        if (voiceIconButton != null) {
            voiceIconButton.setOnClickListener(v -> requestVoiceListening());
        }
    }

    boolean isVoiceMode() {
        return voiceMode;
    }

    boolean syncVoiceModeFromPrefs() {
        voiceMode = VoiceModePreferences.getVoiceMode(activity);
        return voiceMode;
    }

    void disableVoiceMode() {
        if (voiceMode) {
            VoiceModePreferences.setVoiceMode(activity, false);
            activity.stopService(new Intent(activity, VoiceInputService.class));
            voiceMode = false;
        }
    }

    void exitVoiceMode(boolean focusInput) {
        VoiceModePreferences.setVoiceMode(activity, false);
        activity.stopService(new Intent(activity, VoiceInputService.class));
        voiceMode = false;
        ttsController.stop();
        resetVoiceButtonStyle();
        deCompressSearchView();
        if (focusInput && inputEditText != null) {
            inputEditText.requestFocus();
        }
    }

    boolean isRequestInProgress() {
        return requestInProgress;
    }

    void requestVoiceListening() {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    activity,
                    new String[]{Manifest.permission.RECORD_AUDIO},
                    RECORD_AUDIO_PERMISSION_REQUEST_CODE);
        } else {
            startVoiceListening();
        }
    }

    void startVoiceListening() {
        Intent getVoiceIntent = new Intent(activity, VoiceInputService.class);
        getVoiceIntent.putExtra("INTERACTION_MODE", false);
        activity.startService(getVoiceIntent);
        host.onStatusMessage("Listening");
        VoiceModePreferences.setVoiceMode(activity, true);
        voiceMode = true;
        if (inputEditText != null) {
            inputEditText.clearFocus();
        }
        compressSearchView();
    }

    void speakWelcomeMessageAndGetVoice(boolean finishAfterStart) {
        ttsController.speak("Hi");
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    activity,
                    new String[]{Manifest.permission.RECORD_AUDIO},
                    RECORD_AUDIO_PERMISSION_REQUEST_CODE);
            return;
        }
        Looper looper = Looper.myLooper();
        if (looper == null) {
            looper = Looper.getMainLooper();
        }
        new Handler(looper).postDelayed(() -> {
            if (!finishAfterStart && (activity.isFinishing() || activity.isDestroyed())) {
                return;
            }
            try {
                Intent getVoiceIntent = new Intent(activity.getApplicationContext(), VoiceInputService.class);
                getVoiceIntent.putExtra("INTERACTION_MODE", false);
                activity.startService(getVoiceIntent);
            } catch (IllegalStateException e) {
                Log.e(TAG, "Unable to start VoiceInputService", e);
            } finally {
                if (finishAfterStart && !activity.isFinishing() && !activity.isDestroyed()) {
                    activity.finish();
                }
            }
        }, 2000);
    }

    void compressSearchView() {
        host.onClearSuggestions();
        if (decompressSearchViewButton != null) {
            decompressSearchViewButton.setVisibility(View.VISIBLE);
        }
        if (voiceModeSpacer != null) {
            voiceModeSpacer.setVisibility(View.VISIBLE);
        }
        if (attachButton != null) {
            attachButton.setVisibility(View.GONE);
        }
        if (toolModeChipsScroll != null) {
            toolModeChipsScroll.setVisibility(View.GONE);
        }
        if (inputEditText != null) {
            inputEditText.setVisibility(View.GONE);
        }
        if (submitIcon != null) {
            submitIcon.setVisibility(requestInProgress ? View.VISIBLE : View.GONE);
        }
    }

    void deCompressSearchView() {
        if (decompressSearchViewButton != null) {
            decompressSearchViewButton.setVisibility(View.GONE);
        }
        if (voiceModeSpacer != null) {
            voiceModeSpacer.setVisibility(View.GONE);
        }
        if (attachButton != null) {
            attachButton.setVisibility(View.VISIBLE);
        }
        if (toolModeChipsScroll != null) {
            toolModeChipsScroll.setVisibility(View.VISIBLE);
        }
        if (inputEditText != null) {
            inputEditText.setVisibility(View.VISIBLE);
        }
        if (submitIcon != null) {
            submitIcon.setVisibility(View.VISIBLE);
        }
    }

    void setRequestInProgress(boolean inProgress) {
        requestInProgress = inProgress;
        if (progressBar != null) {
            progressBar.setVisibility(inProgress ? View.VISIBLE : View.INVISIBLE);
        }
        if (submitIcon != null) {
            if (inProgress) {
                submitIcon.setVisibility(View.VISIBLE);
                submitIcon.setIconResource(R.drawable.ic_stop);
                submitIcon.setContentDescription("Stop");
                int bgColor = MaterialColors.getColor(
                        submitIcon, com.google.android.material.R.attr.colorErrorContainer, 0xFFF9DEDC);
                int iconColor = MaterialColors.getColor(
                        submitIcon, com.google.android.material.R.attr.colorOnErrorContainer, 0xFF410E0B);
                submitIcon.setBackgroundTintList(ColorStateList.valueOf(bgColor));
                submitIcon.setIconTint(ColorStateList.valueOf(iconColor));
            } else {
                submitIcon.setIconResource(R.drawable.ic_send);
                submitIcon.setContentDescription("Send");
                int bgColor = MaterialColors.getColor(
                        submitIcon, androidx.appcompat.R.attr.colorPrimary, 0xFF1976D2);
                int iconColor = MaterialColors.getColor(
                        submitIcon, com.google.android.material.R.attr.colorOnPrimary, 0xFFFFFFFF);
                submitIcon.setBackgroundTintList(ColorStateList.valueOf(bgColor));
                submitIcon.setIconTint(ColorStateList.valueOf(iconColor));
                boolean inVoiceUi = decompressSearchViewButton != null
                        && decompressSearchViewButton.getVisibility() == View.VISIBLE;
                submitIcon.setVisibility(inVoiceUi ? View.GONE : View.VISIBLE);
            }
        }
    }

    void stopVoiceAndTts() {
        activity.stopService(new Intent(activity, VoiceInputService.class));
        ttsController.stop();
    }

    void handleVoiceIconState(@NonNull String state) {
        if (voiceIconButton == null) {
            return;
        }
        if ("READY".equals(state)) {
            int bgColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorPrimaryContainer);
            int iconColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorOnPrimaryContainer);
            voiceIconButton.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            voiceIconButton.setIconTint(ColorStateList.valueOf(iconColor));
        } else if ("SUCCESS".equals(state)) {
            int bgColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorTertiaryContainer);
            int iconColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorOnTertiaryContainer);
            voiceIconButton.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            voiceIconButton.setIconTint(ColorStateList.valueOf(iconColor));
        } else if ("ERROR".equals(state)) {
            int bgColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorErrorContainer);
            int iconColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorOnErrorContainer);
            voiceIconButton.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            voiceIconButton.setIconTint(ColorStateList.valueOf(iconColor));
        }
    }

    void resetVoiceButtonStyle() {
        if (voiceIconButton == null) {
            return;
        }
        int bgColor = MaterialColors.getColor(
                voiceIconButton, com.google.android.material.R.attr.colorSurfaceContainerHighest);
        int iconColor = MaterialColors.getColor(
                voiceIconButton, com.google.android.material.R.attr.colorOnSurface);
        voiceIconButton.setBackgroundTintList(ColorStateList.valueOf(bgColor));
        voiceIconButton.setIconTint(ColorStateList.valueOf(iconColor));
    }

    void handlePermissionResult(
            int requestCode,
            @NonNull int[] grantResults,
            boolean isInteractive,
            boolean uiInitialized
    ) {
        if (requestCode != RECORD_AUDIO_PERMISSION_REQUEST_CODE) {
            return;
        }
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (!isInteractive) {
                speakWelcomeMessageAndGetVoice(true);
            } else if (uiInitialized) {
                startVoiceListening();
            }
        } else {
            Toast.makeText(
                    activity,
                    "Record audio permission is required to use this feature.",
                    Toast.LENGTH_SHORT).show();
        }
    }

    void release() {
        ttsController.shutdown();
    }
}
