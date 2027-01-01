package com.miqu.android.services.voice;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.miqu.android.services.R;
import com.miqu.android.services.aidl.IMiquVoiceCallback;
import com.miqu.android.services.aidl.IMiquVoiceService;

import org.json.JSONObject;

public class ModelManagerActivity extends AppCompatActivity {
    private static final int REQ_MIC = 101;
    private static final String TEST_STT_ID = "services_test_stt";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private TextView activeTtsText;
    private TextView activeTtsPill;
    private TextView activeSttText;
    private TextView activeSttPill;

    private ImageView micStatusIcon;
    private TextView micSubtitle;
    private TextView micGrantedPill;
    private MaterialButton grantMicBtn;

    private TextView pathText;
    private TextView kittenPill;
    private TextView moonshinePill;
    private TextView kokoroState;
    private TextView zipformerState;
    private View kokoroProgressRow;
    private View zipformerProgressRow;
    private LinearProgressIndicator kokoroProgress;
    private LinearProgressIndicator zipformerProgress;
    private TextView kokoroPercent;
    private TextView zipformerPercent;
    private MaterialButton kokoroBtn;
    private MaterialButton zipformerBtn;

    private MaterialButton testSttBtn;
    private View sttResultContainer;
    private TextView sttStateLabel;
    private TextView sttResultText;

    private ModelDownloadManager downloader;
    private IMiquVoiceService voiceService;
    private boolean bound = false;
    private boolean kittenInstalled = false;
    private boolean kokoroLegacyPresent = false;
    private boolean moonshineInstalled = false;
    private boolean zipformerInstalled = false;
    private boolean busyDownload = false;
    private boolean testListening = false;

    private final IMiquVoiceCallback voiceCallback = new IMiquVoiceCallback.Stub() {
        @Override public void onSpeakStart(String requestId) {}
        @Override public void onSpeakDone(String requestId) {}
        @Override public void onSpeakError(String requestId, String message) {
            mainHandler.post(() -> Toast.makeText(ModelManagerActivity.this, message, Toast.LENGTH_LONG).show());
        }
        @Override public void onListenReady(String requestId) {
            if (!TEST_STT_ID.equals(requestId)) return;
            mainHandler.post(() -> showTranscript("LISTENING", "Speak now…", false));
        }
        @Override public void onListenPartial(String requestId, String text) {
            if (!TEST_STT_ID.equals(requestId)) return;
            mainHandler.post(() -> showTranscript("HEARING", text, false));
        }
        @Override public void onListenFinal(String requestId, String text) {
            if (!TEST_STT_ID.equals(requestId)) return;
            mainHandler.post(() -> {
                resetListenButton();
                showTranscript("TRANSCRIPT", (text == null || text.isEmpty() ? "(no speech detected)" : text), false);
            });
        }
        @Override public void onListenError(String requestId, String message) {
            if (!TEST_STT_ID.equals(requestId)) return;
            mainHandler.post(() -> {
                resetListenButton();
                showTranscript("ERROR", message, true);
            });
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            voiceService = IMiquVoiceService.Stub.asInterface(service);
            bound = true;
            try {
                voiceService.registerCallback(voiceCallback);
            } catch (Exception ignored) {}
            refreshStatus();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            voiceService = null;
            bound = false;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_model_manager);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_refresh) {
                refreshStatus();
                return true;
            }
            return false;
        });

        downloader = new ModelDownloadManager(this);

        activeTtsText = findViewById(R.id.text_active_tts);
        activeTtsPill = findViewById(R.id.pill_active_tts);
        activeSttText = findViewById(R.id.text_active_stt);
        activeSttPill = findViewById(R.id.pill_active_stt);

        micStatusIcon = findViewById(R.id.icon_mic_status);
        micSubtitle = findViewById(R.id.text_mic_subtitle);
        micGrantedPill = findViewById(R.id.pill_mic_granted);
        grantMicBtn = findViewById(R.id.btn_grant_mic);

        pathText = findViewById(R.id.text_models_path);
        kittenPill = findViewById(R.id.pill_kitten_state);
        moonshinePill = findViewById(R.id.pill_moonshine_state);
        kokoroState = findViewById(R.id.text_kokoro_state);
        zipformerState = findViewById(R.id.text_zipformer_state);
        kokoroProgressRow = findViewById(R.id.row_kokoro_progress);
        zipformerProgressRow = findViewById(R.id.row_zipformer_progress);
        kokoroProgress = findViewById(R.id.progress_kokoro);
        zipformerProgress = findViewById(R.id.progress_zipformer);
        kokoroPercent = findViewById(R.id.text_kokoro_percent);
        zipformerPercent = findViewById(R.id.text_zipformer_percent);
        kokoroBtn = findViewById(R.id.btn_kokoro_action);
        zipformerBtn = findViewById(R.id.btn_zipformer_action);

        MaterialButton btnTestTts = findViewById(R.id.btn_test_tts);
        testSttBtn = findViewById(R.id.btn_test_stt);
        sttResultContainer = findViewById(R.id.container_stt_result);
        sttStateLabel = findViewById(R.id.label_stt_state);
        sttResultText = findViewById(R.id.text_stt_result);

        kokoroBtn.setOnClickListener(v -> onKokoroClicked());
        zipformerBtn.setOnClickListener(v -> onZipformerClicked());

        grantMicBtn.setOnClickListener(v -> {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            }
        });

        btnTestTts.setOnClickListener(v -> {
            if (voiceService == null) {
                Toast.makeText(this, "Voice service not connected", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                voiceService.speak("test_utt", "Miqu Services voice engine is working.", "", true);
            } catch (Exception e) {
                Toast.makeText(this, "TTS test failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });

        testSttBtn.setOnClickListener(v -> onTestSttClicked());

        bindService(new Intent(this, MiquVoiceService.class), conn, Context.BIND_AUTO_CREATE);
        refreshStatus();
    }

    private void showTranscript(String label, String text, boolean isError) {
        sttResultContainer.setVisibility(View.VISIBLE);
        sttStateLabel.setText(label);
        int labelColor = isError
                ? MaterialColors.getColor(sttStateLabel, androidx.appcompat.R.attr.colorError)
                : MaterialColors.getColor(sttStateLabel, androidx.appcompat.R.attr.colorPrimary);
        sttStateLabel.setTextColor(labelColor);
        sttResultText.setText(text);
    }

    private void resetListenButton() {
        testListening = false;
        testSttBtn.setText(R.string.voice_test_stt);
        testSttBtn.setIconResource(R.drawable.ic_mic_24);
    }

    private void onTestSttClicked() {
        if (voiceService == null) {
            Toast.makeText(this, "Voice service not connected", Toast.LENGTH_SHORT).show();
            return;
        }
        if (testListening) {
            resetListenButton();
            try {
                voiceService.stopListening();
            } catch (Exception ignored) {}
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        testListening = true;
        testSttBtn.setText(R.string.voice_stop_stt);
        testSttBtn.setIconResource(R.drawable.ic_stop_24);
        showTranscript("STARTING", "Initializing recognizer…", false);
        try {
            voiceService.startListening(TEST_STT_ID, "");
        } catch (Exception e) {
            resetListenButton();
            showTranscript("ERROR", String.valueOf(e.getMessage()), true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC) {
            refreshStatus();
        }
    }

    private void onKokoroClicked() {
        if (busyDownload) return;
        if (kittenInstalled) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Remove KittenTTS micro?")
                    .setMessage("Deletes the ~49 MB offline TTS model. Android system TTS will be used as fallback.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove", (d, w) -> {
                        downloader.deleteDir(downloader.getKittenDir());
                        Toast.makeText(this, "Removed KittenTTS micro", Toast.LENGTH_SHORT).show();
                        refreshStatus();
                    })
                    .show();
            return;
        }
        busyDownload = true;
        kokoroBtn.setEnabled(false);
        zipformerBtn.setEnabled(false);
        kokoroProgressRow.setVisibility(View.VISIBLE);
        kokoroProgress.setProgress(0);
        kokoroPercent.setText("0%");
        kokoroState.setText("Starting download…");
        setPillStyle(kittenPill, "Downloading", com.google.android.material.R.attr.colorSecondaryContainer, com.google.android.material.R.attr.colorOnSecondaryContainer);

        downloader.downloadKitten(new ModelDownloadManager.Callback() {
            @Override
            public void onProgress(String stage, int percent) {
                kokoroState.setText(stage);
                kokoroProgress.setProgress(percent);
                kokoroPercent.setText(percent + "%");
            }

            @Override
            public void onSuccess() {
                busyDownload = false;
                kokoroProgressRow.setVisibility(View.GONE);
                kokoroBtn.setEnabled(true);
                zipformerBtn.setEnabled(true);
                Toast.makeText(ModelManagerActivity.this, "KittenTTS micro installed", Toast.LENGTH_SHORT).show();
                refreshStatus();
            }

            @Override
            public void onError(String message) {
                busyDownload = false;
                kokoroProgressRow.setVisibility(View.GONE);
                kokoroBtn.setEnabled(true);
                zipformerBtn.setEnabled(true);
                kokoroState.setText("Failed: " + message);
                setPillStyle(kittenPill, "Failed", com.google.android.material.R.attr.colorErrorContainer, com.google.android.material.R.attr.colorOnErrorContainer);
                Toast.makeText(ModelManagerActivity.this, "Download failed: " + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void onZipformerClicked() {
        if (busyDownload) return;
        if (moonshineInstalled) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Remove Moonshine Base?")
                    .setMessage("Deletes the ~106 MB offline STT model. Android speech recognition will be used as fallback.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove", (d, w) -> {
                        downloader.deleteDir(downloader.getMoonshineDir());
                        Toast.makeText(this, "Removed Moonshine Base", Toast.LENGTH_SHORT).show();
                        refreshStatus();
                    })
                    .show();
            return;
        }
        busyDownload = true;
        kokoroBtn.setEnabled(false);
        zipformerBtn.setEnabled(false);
        zipformerProgressRow.setVisibility(View.VISIBLE);
        zipformerProgress.setProgress(0);
        zipformerPercent.setText("0%");
        zipformerState.setText("Starting download…");
        setPillStyle(moonshinePill, "Downloading", com.google.android.material.R.attr.colorSecondaryContainer, com.google.android.material.R.attr.colorOnSecondaryContainer);

        downloader.downloadMoonshine(new ModelDownloadManager.Callback() {
            @Override
            public void onProgress(String stage, int percent) {
                zipformerState.setText(stage);
                zipformerProgress.setProgress(percent);
                zipformerPercent.setText(percent + "%");
            }

            @Override
            public void onSuccess() {
                busyDownload = false;
                zipformerProgressRow.setVisibility(View.GONE);
                kokoroBtn.setEnabled(true);
                zipformerBtn.setEnabled(true);
                Toast.makeText(ModelManagerActivity.this, "Moonshine Base installed", Toast.LENGTH_SHORT).show();
                refreshStatus();
            }

            @Override
            public void onError(String message) {
                busyDownload = false;
                zipformerProgressRow.setVisibility(View.GONE);
                kokoroBtn.setEnabled(true);
                zipformerBtn.setEnabled(true);
                zipformerState.setText("Failed: " + message);
                setPillStyle(moonshinePill, "Failed", com.google.android.material.R.attr.colorErrorContainer, com.google.android.material.R.attr.colorOnErrorContainer);
                Toast.makeText(ModelManagerActivity.this, "Download failed: " + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void refreshStatus() {
        pathText.setText(downloader.getModelsRoot().getAbsolutePath());

        boolean micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        if (micOk) {
            int bg = MaterialColors.getColor(micStatusIcon, com.google.android.material.R.attr.colorPrimaryContainer);
            int fg = MaterialColors.getColor(micStatusIcon, com.google.android.material.R.attr.colorOnPrimaryContainer);
            micStatusIcon.setBackgroundTintList(ColorStateList.valueOf(bg));
            micStatusIcon.setColorFilter(fg);
            micSubtitle.setText("Ready for voice recognition & live tests");
            micGrantedPill.setVisibility(View.VISIBLE);
            grantMicBtn.setVisibility(View.GONE);
        } else {
            int bg = MaterialColors.getColor(micStatusIcon, com.google.android.material.R.attr.colorErrorContainer);
            int fg = MaterialColors.getColor(micStatusIcon, com.google.android.material.R.attr.colorOnErrorContainer);
            micStatusIcon.setBackgroundTintList(ColorStateList.valueOf(bg));
            micStatusIcon.setColorFilter(fg);
            micSubtitle.setText("Required for offline speech-to-text");
            micGrantedPill.setVisibility(View.GONE);
            grantMicBtn.setVisibility(View.VISIBLE);
        }

        if (voiceService == null) {
            activeTtsText.setText("Connecting…");
            activeSttText.setText("Connecting…");
            return;
        }
        try {
            JSONObject o = new JSONObject(voiceService.getStatusJson());
            kittenInstalled = o.optBoolean("kitten_installed", false);
            kokoroLegacyPresent = o.optBoolean("kokoro_legacy_present", false);
            moonshineInstalled = o.optBoolean("moonshine_installed", false);
            zipformerInstalled = o.optBoolean("zipformer_installed", false);

            String ttsBackend = o.optString("tts_backend", "unknown");
            String sttBackend = o.optString("stt_backend", "unknown");

            activeTtsText.setText(shortBackendName(ttsBackend));
            activeSttText.setText(shortBackendName(sttBackend));

            if (kittenInstalled) {
                setPillStyle(activeTtsPill, "Offline", com.google.android.material.R.attr.colorPrimaryContainer, com.google.android.material.R.attr.colorOnPrimaryContainer);
            } else {
                setNeutralPill(activeTtsPill, "Fallback");
            }
            if (moonshineInstalled || zipformerInstalled) {
                setPillStyle(activeSttPill, "Offline", com.google.android.material.R.attr.colorPrimaryContainer, com.google.android.material.R.attr.colorOnPrimaryContainer);
            } else {
                setNeutralPill(activeSttPill, "Fallback");
            }

            if (!busyDownload) {
                if (kittenInstalled) {
                    setPillStyle(kittenPill, "Installed", com.google.android.material.R.attr.colorPrimaryContainer, com.google.android.material.R.attr.colorOnPrimaryContainer);
                    kokoroState.setText("Active offline engine for text-to-speech");
                    styleRemoveButton(kokoroBtn, "Remove pack");
                } else {
                    if (kokoroLegacyPresent) {
                        setPillStyle(kittenPill, "Upgrade", com.google.android.material.R.attr.colorErrorContainer, com.google.android.material.R.attr.colorOnErrorContainer);
                        kokoroState.setText("Legacy Kokoro (342 MB) detected — upgrade for faster TTS");
                    } else {
                        setNeutralPill(kittenPill, "Not installed");
                        kokoroState.setText("Lexicon-based · no espeak-ng required");
                    }
                    styleDownloadButton(kokoroBtn, "Download pack (~49 MB)");
                }

                if (moonshineInstalled) {
                    setPillStyle(moonshinePill, "Installed", com.google.android.material.R.attr.colorPrimaryContainer, com.google.android.material.R.attr.colorOnPrimaryContainer);
                    zipformerState.setText("Active high-accuracy offline speech recognizer");
                    styleRemoveButton(zipformerBtn, "Remove pack");
                } else {
                    if (zipformerInstalled) {
                        setPillStyle(moonshinePill, "Upgrade", com.google.android.material.R.attr.colorErrorContainer, com.google.android.material.R.attr.colorOnErrorContainer);
                        zipformerState.setText("Legacy 20M Zipformer installed — upgrade for higher accuracy");
                    } else {
                        setNeutralPill(moonshinePill, "Not installed");
                        zipformerState.setText("2026 quantized · low latency on CPU");
                    }
                    styleDownloadButton(zipformerBtn, "Download pack (~106 MB)");
                }
            }
        } catch (Exception e) {
            activeTtsText.setText("Error");
            activeSttText.setText("Error");
        }
    }

    private static String shortBackendName(String raw) {
        if (raw.contains("KittenTTS")) return "KittenTTS micro";
        if (raw.contains("Moonshine")) return "Moonshine Base";
        if (raw.contains("Zipformer")) return "Zipformer (legacy)";
        if (raw.contains("TTS")) return "Android TTS";
        if (raw.contains("SpeechRecognizer")) return "Android Speech";
        return raw;
    }

    private void styleDownloadButton(MaterialButton btn, String label) {
        btn.setText(label);
        btn.setIconResource(R.drawable.ic_download_24);
        int bg = MaterialColors.getColor(btn, androidx.appcompat.R.attr.colorPrimary);
        int fg = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorOnPrimary);
        btn.setBackgroundTintList(ColorStateList.valueOf(bg));
        btn.setTextColor(fg);
        btn.setIconTint(ColorStateList.valueOf(fg));
    }

    private void styleRemoveButton(MaterialButton btn, String label) {
        btn.setText(label);
        btn.setIconResource(R.drawable.ic_delete_24);
        int bg = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorErrorContainer);
        int fg = MaterialColors.getColor(btn, com.google.android.material.R.attr.colorOnErrorContainer);
        btn.setBackgroundTintList(ColorStateList.valueOf(bg));
        btn.setTextColor(fg);
        btn.setIconTint(ColorStateList.valueOf(fg));
    }

    private void setPillStyle(TextView pill, String text, int bgColorRes, int fgColorRes) {
        pill.setText(text);
        pill.setBackgroundTintList(ColorStateList.valueOf(MaterialColors.getColor(pill, bgColorRes)));
        pill.setTextColor(MaterialColors.getColor(pill, fgColorRes));
    }

    private void setNeutralPill(TextView pill, String text) {
        int bg = MaterialColors.getColor(pill, com.google.android.material.R.attr.colorSurfaceContainerHigh);
        int fg = MaterialColors.getColor(pill, com.google.android.material.R.attr.colorOnSurfaceVariant);
        pill.setText(text);
        pill.setBackgroundTintList(ColorStateList.valueOf(bg));
        pill.setTextColor(fg);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (downloader != null) {
            downloader.shutdown();
        }
        if (voiceService != null) {
            try {
                voiceService.unregisterCallback(voiceCallback);
            } catch (Exception ignored) {}
        }
        if (bound) {
            unbindService(conn);
            bound = false;
        }
    }
}
